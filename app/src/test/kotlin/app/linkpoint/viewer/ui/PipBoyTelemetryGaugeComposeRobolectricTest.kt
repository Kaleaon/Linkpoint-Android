package app.linkpoint.viewer.ui

import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.SimTelemetry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.viewer.R
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.localizedShortLabel
import app.linkpoint.viewer.readAppLocaleCatalogText
import app.linkpoint.viewer.theme.CrtStatus
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalCrtEffectsEnabled
import app.linkpoint.viewer.theme.LocalCrtStatus
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PipBoyTelemetryGaugeComposeRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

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
        val jaXml = readAppLocaleCatalogText("src/main/res/values-ja/strings_shell.xml")
        val koXml = readAppLocaleCatalogText("src/main/res/values-ko/strings_shell.xml")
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
                    title = "Inventory",
                    subtitle = "Connected",
                    balance = "L$ 1,250",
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
            val _ = composeRule.onNode(inTelemetryBar and hasText("リンク")).assertIsDisplayed()
            val _ = composeRule.onNode(inTelemetryBar and hasText(expectedBusyShort)).assertIsDisplayed()
            composeRule.onAllNodes(inTelemetryBar and hasText(verboseBusy)).assertCountEquals(0)

            // Non-English BUSY must light 5 bars (not 8) when no degraded telemetry sample is present.
            for (i in 0 until 5) {
                val _ = composeRule.onNode(hasTestTag("shell_pipboy_link_bar_filled_$i"), useUnmergedTree = true).assertIsDisplayed()
            }
            for (i in 5 until 8) {
                val _ = composeRule.onNode(hasTestTag("shell_pipboy_link_bar_empty_$i"), useUnmergedTree = true).assertIsDisplayed()
            }

            // Live degraded telemetry lowers the gauge further (5 - 2 loss = 3 filled bars).
            setSessionFlow(
                app.host.session,
                "_simTelemetry",
                SimTelemetry(simFps = 45f, packetLossRatio = 0.08f, updatedAtMs = 2_000L),
            )
            composeRule.waitForIdle()
            for (i in 0 until 3) {
                val _ = composeRule.onNode(hasTestTag("shell_pipboy_link_bar_filled_$i"), useUnmergedTree = true).assertIsDisplayed()
            }
            for (i in 3 until 8) {
                val _ = composeRule.onNode(hasTestTag("shell_pipboy_link_bar_empty_$i"), useUnmergedTree = true).assertIsDisplayed()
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
            val posLabelNode = composeRule.onNode(inTelemetryBar and hasText("POS"), useUnmergedTree = true)
            val _ = posLabelNode.assertIsDisplayed()
            val _ = composeRule.onNode(inTelemetryBar and hasText("—"), useUnmergedTree = true).assertIsDisplayed()

            // Live avatar coordinates update the POS cell and render without visual overflow in the 2x2 grid.
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", Vec3(128.4f, 127.6f, 24.2f))
            composeRule.waitForIdle()
            val posValueNode = composeRule.onNode(inTelemetryBar and hasText("128,128,24"), useUnmergedTree = true)
            val _ = posValueNode.assertIsDisplayed()
            posValueNode.assertNoTextVisualOverflow("POS coordinate 128,128,24 at 1.0x font scale on 360dp")

            val posLabelBounds = posLabelNode.getUnclippedBoundsInRoot()
            val posValueBounds = posValueNode.getUnclippedBoundsInRoot()
            val balanceLabelBounds = composeRule.onNode(inTelemetryBar and hasText("L$"), useUnmergedTree = true)
                .assertIsDisplayed()
                .getUnclippedBoundsInRoot()
            assertTrue(
                "POS label and coordinate value must maintain horizontal separation on 360dp phones at 1.0x",
                posLabelBounds.right < posValueBounds.left,
            )
            assertTrue(
                "360dp phone at 1.0x must use the 2x2 telemetry grid so L$ wraps onto row 2 below POS",
                balanceLabelBounds.top > posLabelBounds.bottom,
            )
            assertTrue("Coordinate value must remain within telemetry bar bounds", posValueBounds.right <= barBounds.right)

            // 4-digit altitude coordinates also fit without clipping on 360dp at 1.0x.
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", Vec3(255f, 255f, 4096f))
            composeRule.waitForIdle()
            val posHighNode = composeRule.onNode(inTelemetryBar and hasText("255,255,4096"), useUnmergedTree = true)
            val _ = posHighNode.assertIsDisplayed()
            posHighNode.assertNoTextVisualOverflow("POS coordinate 255,255,4096 at 1.0x font scale on 360dp")

            // ONLINE without degraded sample lights all 8 gauge bars.
            for (i in 0 until 8) {
                val _ = composeRule.onNode(hasTestTag("shell_pipboy_link_bar_filled_$i"), useUnmergedTree = true).assertIsDisplayed()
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
                val _ = composeRule.onNode(inRailTelemetry and hasTestTag("shell_pipboy_link_bar_filled_$i"), useUnmergedTree = true).assertIsDisplayed()
            }
            for (i in 5 until 8) {
                val _ = composeRule.onNode(inRailTelemetry and hasTestTag("shell_pipboy_link_bar_empty_$i"), useUnmergedTree = true).assertIsDisplayed()
            }

            // Degraded live telemetry lowers the rail gauge further (5 - 2 loss = 3 filled bars).
            setSessionFlow(
                app.host.session,
                "_simTelemetry",
                SimTelemetry(simFps = 45f, packetLossRatio = 0.08f, updatedAtMs = 2_000L),
            )
            composeRule.waitForIdle()
            for (i in 0 until 3) {
                val _ = composeRule.onNode(inRailTelemetry and hasTestTag("shell_pipboy_link_bar_filled_$i"), useUnmergedTree = true).assertIsDisplayed()
            }
            for (i in 3 until 8) {
                val _ = composeRule.onNode(inRailTelemetry and hasTestTag("shell_pipboy_link_bar_empty_$i"), useUnmergedTree = true).assertIsDisplayed()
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
                val _ = composeRule.onNode(inRailTelemetry and hasTestTag("shell_pipboy_link_bar_filled_$i"), useUnmergedTree = true).assertIsDisplayed()
            }
        } finally {
            app.host.setPresenceStatus(PresenceStatus.ONLINE)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", null)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compact360dpTelemetryBarSwitchesToTwoByTwoGridAt15xAnd20xFontScales() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeFontScale by mutableFloatStateOf(1.5f)
        try {
            app.host.setPresenceStatus(PresenceStatus.ONLINE)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", Vec3(128.4f, 127.6f, 24.2f))

            composeRule.setContent {
                val baseDensity = LocalDensity.current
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
                CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = activeFontScale)) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                        PipBoyConsoleShell(state) { Text("PipBoy body") }
                    }
                }
            }

            val inTelemetryBar = hasAnyAncestor(hasTestTag("shell_pipboy_telemetry_bar"))
            for (scale in listOf(1.5f, 2.0f)) {
                composeRule.runOnUiThread { activeFontScale = scale }
                composeRule.waitForIdle()

                val barBounds = composeRule.onNode(hasTestTag("shell_pipboy_telemetry_bar")).getUnclippedBoundsInRoot()
                assertTrue("Telemetry bar at ${scale}x must fit within 360dp width", barBounds.right <= 360.dp)

                val posLabel = composeRule.onNode(inTelemetryBar and hasText("POS"), useUnmergedTree = true).assertIsDisplayed()
                val posValue = composeRule.onNode(inTelemetryBar and hasText("128,128,24"), useUnmergedTree = true).assertIsDisplayed()
                val linkLabel = composeRule.onNode(inTelemetryBar and hasText("LINK"), useUnmergedTree = true).assertIsDisplayed()
                val balanceLabel = composeRule.onNode(inTelemetryBar and hasText("L$"), useUnmergedTree = true).assertIsDisplayed()
                val balanceValue = composeRule.onNode(inTelemetryBar and hasText("42,500"), useUnmergedTree = true).assertIsDisplayed()
                val crtLabel = composeRule.onNode(inTelemetryBar and hasText("CRT"), useUnmergedTree = true).assertIsDisplayed()

                val posLabelBounds = posLabel.getUnclippedBoundsInRoot()
                val posValueBounds = posValue.getUnclippedBoundsInRoot()
                val linkLabelBounds = linkLabel.getUnclippedBoundsInRoot()
                val balanceLabelBounds = balanceLabel.getUnclippedBoundsInRoot()
                val balanceValueBounds = balanceValue.getUnclippedBoundsInRoot()
                val crtLabelBounds = crtLabel.getUnclippedBoundsInRoot()

                // Row 1: POS on left, LINK on right; cells stack vertically at 1.5x and 2.0x on 360dp.
                assertTrue("At ${scale}x POS label must stack above value", posLabelBounds.bottom <= posValueBounds.top)
                assertTrue("At ${scale}x LINK must sit to the right of POS on row 1", linkLabelBounds.left > posValueBounds.right)
                // Row 2: L$ on left, CRT on right, positioned below row 1 and stacked vertically.
                assertTrue("At ${scale}x L$ must wrap onto row 2 below POS", balanceLabelBounds.top > posValueBounds.bottom)
                assertTrue("At ${scale}x L$ label must stack above balance value", balanceLabelBounds.bottom <= balanceValueBounds.top)
                assertTrue("At ${scale}x CRT must sit to the right of L$ on row 2", crtLabelBounds.left > balanceValueBounds.right)
                assertTrue("At ${scale}x CRT must wrap onto row 2 below LINK", crtLabelBounds.top > linkLabelBounds.bottom)

                posValue.assertNoTextVisualOverflow("POS coordinate 128,128,24 at ${scale}x font scale")
                balanceValue.assertNoTextVisualOverflow("L$ balance 42,500 at ${scale}x font scale")
            }

            // 4-digit altitude also fits without visual overflow when stacked at 2.0x on 360dp.
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", Vec3(255f, 255f, 4096f))
            composeRule.waitForIdle()
            val posHighValue = composeRule.onNode(inTelemetryBar and hasText("255,255,4096"), useUnmergedTree = true).assertIsDisplayed()
            posHighValue.assertNoTextVisualOverflow("POS coordinate 255,255,4096 at 2.0x font scale")
        } finally {
            app.host.setPresenceStatus(PresenceStatus.ONLINE)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", null)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun telemetryCellsExposeMergedTalkBackSemanticsWithSignalStrengthAndUnavailableFallback() {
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
            val unavailable = app.getString(R.string.shell_pipboy_telemetry_unavailable)
            val expectedPosUnavailableCd = app.getString(R.string.shell_pipboy_telemetry_cell_cd, "POS", unavailable)
            val expectedBalanceCd = app.getString(R.string.shell_pipboy_telemetry_cell_cd, "L$", "42,500")
            val expectedCrtCd = app.getString(
                R.string.shell_pipboy_telemetry_cell_cd,
                app.getString(R.string.shell_pipboy_telemetry_crt),
                app.getString(R.string.shell_state_on),
            )
            val onlineShort = PresenceStatus.ONLINE.localizedShortLabel(app).uppercase(Locale.getDefault())
            val expectedLinkFullCd = app.getString(
                R.string.shell_pipboy_telemetry_link_cd,
                app.getString(R.string.shell_design_pack_link),
                onlineShort,
                8,
                8,
            )

            // Merged TalkBack stops announce explicit unavailable state, 8-bar signal strength, balance, and CRT.
            val _ = composeRule.onNode(inTelemetryBar and hasContentDescription(expectedPosUnavailableCd)).assertIsDisplayed()
            val _ = composeRule.onNode(inTelemetryBar and hasContentDescription(expectedLinkFullCd)).assertIsDisplayed()
            val _ = composeRule.onNode(inTelemetryBar and hasContentDescription(expectedBalanceCd)).assertIsDisplayed()
            val _ = composeRule.onNode(inTelemetryBar and hasContentDescription(expectedCrtCd)).assertIsDisplayed()

            // Live coordinates and degraded link telemetry update merged TalkBack descriptions.
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", Vec3(128.4f, 127.6f, 24.2f))
            setSessionFlow(
                app.host.session,
                "_simTelemetry",
                SimTelemetry(simFps = 45f, packetLossRatio = 0.08f, updatedAtMs = 2_000L),
            )
            composeRule.waitForIdle()

            val expectedPosLiveCd = app.getString(R.string.shell_pipboy_telemetry_cell_cd, "POS", "128,128,24")
            val expectedLinkDegradedCd = app.getString(
                R.string.shell_pipboy_telemetry_link_cd,
                app.getString(R.string.shell_design_pack_link),
                onlineShort,
                6,
                8,
            )
            val _ = composeRule.onNode(inTelemetryBar and hasContentDescription(expectedPosLiveCd)).assertIsDisplayed()
            val _ = composeRule.onNode(inTelemetryBar and hasContentDescription(expectedLinkDegradedCd)).assertIsDisplayed()
            val _ = composeRule.onNode(
                inTelemetryBar and hasTestTag("shell_pipboy_link_gauge_bars"),
                useUnmergedTree = true,
            ).assertIsDisplayed()
        } finally {
            app.host.setPresenceStatus(PresenceStatus.ONLINE)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", null)
        }
    }

    @Test
    fun wideCompactHeightRailTelemetryDisplaysLivePosCoordinatesAndUnavailableFallback() {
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
            val unavailable = app.getString(R.string.shell_pipboy_telemetry_unavailable)
            val expectedPosUnavailableCd = app.getString(R.string.shell_pipboy_telemetry_cell_cd, "POS", unavailable)
            val _ = composeRule.onNode(inRailTelemetry and hasContentDescription(expectedPosUnavailableCd)).assertIsDisplayed()

            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", Vec3(64.2f, 192.8f, 31.4f))
            composeRule.waitForIdle()

            val expectedPosLiveCd = app.getString(R.string.shell_pipboy_telemetry_cell_cd, "POS", "64,193,31")
            val _ = composeRule.onNode(inRailTelemetry and hasContentDescription(expectedPosLiveCd)).assertIsDisplayed()
            val pos64Node = composeRule.onNode(inRailTelemetry and hasText("64,193,31"), useUnmergedTree = true).assertIsDisplayed()
            pos64Node.assertNoTextVisualOverflow("Pip-Boy rail POS coordinate 64,193,31")

            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", Vec3(128.4f, 127.6f, 24.2f))
            composeRule.waitForIdle()

            val expectedPos128Cd = app.getString(R.string.shell_pipboy_telemetry_cell_cd, "POS", "128,128,24")
            val _ = composeRule.onNode(inRailTelemetry and hasContentDescription(expectedPos128Cd)).assertIsDisplayed()
            val pos128Node = composeRule.onNode(inRailTelemetry and hasText("128,128,24"), useUnmergedTree = true).assertIsDisplayed()
            pos128Node.assertNoTextVisualOverflow("Pip-Boy rail POS coordinate 128,128,24")

            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", Vec3(255f, 255f, 4096f))
            composeRule.waitForIdle()

            val expectedPosHighCd = app.getString(R.string.shell_pipboy_telemetry_cell_cd, "POS", "255,255,4096")
            val _ = composeRule.onNode(inRailTelemetry and hasContentDescription(expectedPosHighCd)).assertIsDisplayed()
            val posHighNode = composeRule.onNode(inRailTelemetry and hasText("255,255,4096"), useUnmergedTree = true).assertIsDisplayed()
            posHighNode.assertNoTextVisualOverflow("Pip-Boy rail POS coordinate 255,255,4096")
        } finally {
            app.host.setPresenceStatus(PresenceStatus.ONLINE)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", null)
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun forceRtlTelemetryStripIsolatesLindenPrefixAndAvoidsPosClipping() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        try {
            app.host.setPresenceStatus(PresenceStatus.ONLINE)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", Vec3(128.4f, 127.6f, 24.2f))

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
                    selectedDestination = NavDestination.INVENTORY,
                    onSelectDestination = {},
                )
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                        PipBoyConsoleShell(state) { Text("PipBoy body") }
                    }
                }
            }

            val inTelemetryBar = hasAnyAncestor(hasTestTag("shell_pipboy_telemetry_bar"))
            val _ = composeRule.onNode(inTelemetryBar and hasText("\u2066L$\u2069"), useUnmergedTree = true).assertIsDisplayed()
            composeRule.onAllNodes(inTelemetryBar and hasText("L$"), useUnmergedTree = true).assertCountEquals(0)
            val posValueNode = composeRule.onNode(inTelemetryBar and hasText("128,128,24"), useUnmergedTree = true).assertIsDisplayed()
            posValueNode.assertNoTextVisualOverflow("POS coordinate 128,128,24 in RTL on 360dp")
        } finally {
            app.host.setPresenceStatus(PresenceStatus.ONLINE)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", null)
        }
    }

    @Test
    fun forceRtlRailTelemetryBlockIsolatesLindenPrefix() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        try {
            app.host.setPresenceStatus(PresenceStatus.ONLINE)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", Vec3(128f, 128f, 25f))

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
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                        PipBoyConsoleShell(state) { Text("PipBoy body") }
                    }
                }
            }

            val _ = composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").performScrollTo()
            composeRule.waitForIdle()
            val inRailTelemetry = hasAnyAncestor(hasTestTag("shell_pipboy_rail_telemetry"))
            val _ = composeRule.onNode(inRailTelemetry and hasText("\u2066L$\u2069"), useUnmergedTree = true).assertIsDisplayed()
            composeRule.onAllNodes(inRailTelemetry and hasText("L$"), useUnmergedTree = true).assertCountEquals(0)
        } finally {
            app.host.setPresenceStatus(PresenceStatus.ONLINE)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", null)
        }
    }

    @Test
    fun resolvePipBoyShellCrtStatusPreservesPausePrecedenceOverWorldViewportSuppression() {
        assertEquals(
            CrtStatus.SUPPRESSED_VIEWPORT,
            resolvePipBoyShellCrtStatus(CrtStatus.ON, NavDestination.WORLD),
        )
        assertEquals(
            CrtStatus.ON,
            resolvePipBoyShellCrtStatus(CrtStatus.ON, NavDestination.INVENTORY),
        )
        assertEquals(
            CrtStatus.PAUSED_POWER,
            resolvePipBoyShellCrtStatus(CrtStatus.PAUSED_POWER, NavDestination.WORLD),
        )
        assertEquals(
            CrtStatus.PAUSED_A11Y,
            resolvePipBoyShellCrtStatus(CrtStatus.PAUSED_A11Y, NavDestination.WORLD),
        )
        assertEquals(
            CrtStatus.OFF,
            resolvePipBoyShellCrtStatus(CrtStatus.OFF, NavDestination.WORLD),
        )
    }

    @Test
    fun pipBoyTelemetryStripAndRailReflectPausedAndWorldSuppressedCrtStatesWithTalkBackDescriptions() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var crtStatus by mutableStateOf(CrtStatus.ON)
        var selectedDestination by mutableStateOf(NavDestination.WORLD)
        var isWide by mutableStateOf(true)

        composeRule.setContent {
            val snack = remember { SnackbarHostState() }
            val state = ShellChromeState(
                title = "World",
                subtitle = "Connected",
                balance = "L$ 1,250",
                isWide = isWide,
                isCompactHeight = isWide,
                snack = snack,
                host = app.host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selectedDestination,
                onSelectDestination = {},
            )
            LinkpointTheme(palette = Palettes.byKey("pipboy"), layout = LayoutPacks.byKey("pipboy")) {
                CompositionLocalProvider(
                    LocalCrtStatus provides crtStatus,
                    LocalCrtEffectsEnabled provides (crtStatus == CrtStatus.ON),
                ) {
                    PipBoyConsoleShell(state) { Text("PipBoy body") }
                }
            }
        }

        val state3dOff = app.getString(R.string.shell_state_3d_off)
        val statePaused = app.getString(R.string.shell_state_paused)
        val cdViewport = app.getString(R.string.shell_crt_status_suppressed_viewport_cd)
        val cdPower = app.getString(R.string.shell_crt_status_paused_power_cd)
        val cdA11y = app.getString(R.string.shell_crt_status_paused_a11y_cd)

        // Wide rail on World tab with CRT ON -> shows 3D OFF, hides overlay, announces full TalkBack description
        val _ = composeRule.onNodeWithTag("shell_pipboy_rail_telemetry").performScrollTo()
        composeRule.waitForIdle()
        val inRailTelemetry = hasAnyAncestor(hasTestTag("shell_pipboy_rail_telemetry"))
        val _ = composeRule.onNode(inRailTelemetry and hasText(state3dOff), useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNode(inRailTelemetry and hasContentDescription(cdViewport)).assertIsDisplayed()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()

        // Power pause on World tab preserves PAUSED precedence over 3D OFF
        crtStatus = CrtStatus.PAUSED_POWER
        composeRule.waitForIdle()
        val _ = composeRule.onNode(inRailTelemetry and hasText(statePaused), useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNode(inRailTelemetry and hasContentDescription(cdPower)).assertIsDisplayed()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()

        // Compact top telemetry strip on non-World tab under accessibility pause -> shows PAUSED + spoken a11y description
        isWide = false
        selectedDestination = NavDestination.INVENTORY
        crtStatus = CrtStatus.PAUSED_A11Y
        composeRule.waitForIdle()
        val inTelemetryBar = hasAnyAncestor(hasTestTag("shell_pipboy_telemetry_bar"))
        val _ = composeRule.onNode(inTelemetryBar and hasText(statePaused), useUnmergedTree = true).assertIsDisplayed()
        val _ = composeRule.onNode(inTelemetryBar and hasContentDescription(cdA11y)).assertIsDisplayed()
        composeRule.onNodeWithTag("pipboy_crt_scanline_overlay").assertDoesNotExist()
    }

    @Test
    fun phone384dpTelemetryBarUsesTwoByTwoGridWithoutVisualOverflowAt10xAnd13x() {
        assertPhoneWidthTelemetryTwoByTwoWithoutOverflow(
            qualifiers = "w384dp-h800dp",
            maxWidthDp = 384,
        )
    }

    @Test
    fun phone412dpTelemetryBarUsesTwoByTwoGridWithoutVisualOverflowAt10xAnd13x() {
        assertPhoneWidthTelemetryTwoByTwoWithoutOverflow(
            qualifiers = "w412dp-h800dp",
            maxWidthDp = 412,
        )
    }

    private fun assertPhoneWidthTelemetryTwoByTwoWithoutOverflow(
        qualifiers: String,
        maxWidthDp: Int,
    ) {
        RuntimeEnvironment.setQualifiers(qualifiers)
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        var activeFontScale by mutableFloatStateOf(1.0f)
        try {
            app.host.setPresenceStatus(PresenceStatus.ONLINE)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", Vec3(255f, 255f, 4096f))

            composeRule.setContent {
                val baseDensity = LocalDensity.current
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
                CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, fontScale = activeFontScale)) {
                    LinkpointTheme(palette = Palettes.ALL.first(), layout = LayoutPacks.byKey("pipboy")) {
                        PipBoyConsoleShell(state) { Text("PipBoy body") }
                    }
                }
            }

            val inTelemetryBar = hasAnyAncestor(hasTestTag("shell_pipboy_telemetry_bar"))
            val crtOnText = app.getString(R.string.shell_state_on)
            for (scale in listOf(1.0f, 1.3f)) {
                composeRule.runOnUiThread { activeFontScale = scale }
                composeRule.waitForIdle()

                val barBounds = composeRule.onNode(hasTestTag("shell_pipboy_telemetry_bar")).getUnclippedBoundsInRoot()
                assertTrue(
                    "Telemetry bar at ${maxWidthDp}dp ${scale}x must fit within ${maxWidthDp}dp width",
                    barBounds.right <= maxWidthDp.dp,
                )

                val posLabel = composeRule.onNode(inTelemetryBar and hasText("POS"), useUnmergedTree = true).assertIsDisplayed()
                val posValue = composeRule.onNode(inTelemetryBar and hasText("255,255,4096"), useUnmergedTree = true).assertIsDisplayed()
                val linkLabel = composeRule.onNode(inTelemetryBar and hasText("LINK"), useUnmergedTree = true).assertIsDisplayed()
                val balanceLabel = composeRule.onNode(inTelemetryBar and hasText("L$"), useUnmergedTree = true).assertIsDisplayed()
                val balanceValue = composeRule.onNode(inTelemetryBar and hasText("42,500"), useUnmergedTree = true).assertIsDisplayed()
                val crtLabel = composeRule.onNode(inTelemetryBar and hasText("CRT"), useUnmergedTree = true).assertIsDisplayed()
                val crtValue = composeRule.onNode(inTelemetryBar and hasText(crtOnText), useUnmergedTree = true).assertIsDisplayed()

                val posLabelBounds = posLabel.getUnclippedBoundsInRoot()
                val posValueBounds = posValue.getUnclippedBoundsInRoot()
                val linkLabelBounds = linkLabel.getUnclippedBoundsInRoot()
                val balanceLabelBounds = balanceLabel.getUnclippedBoundsInRoot()
                val balanceValueBounds = balanceValue.getUnclippedBoundsInRoot()
                val crtLabelBounds = crtLabel.getUnclippedBoundsInRoot()
                val crtValueBounds = crtValue.getUnclippedBoundsInRoot()

                // Row 1: POS on left, LINK on right (unstacked inline label/value at 1.0x and 1.3x).
                assertTrue(
                    "At ${maxWidthDp}dp ${scale}x POS label and value must stay inline with horizontal separation",
                    posLabelBounds.right < posValueBounds.left,
                )
                assertTrue(
                    "At ${maxWidthDp}dp ${scale}x LINK must sit to the right of POS on row 1",
                    linkLabelBounds.left > posValueBounds.right,
                )
                // Row 2: L$ on left, CRT on right, positioned below row 1.
                assertTrue(
                    "At ${maxWidthDp}dp ${scale}x L$ must wrap onto row 2 below POS",
                    balanceLabelBounds.top > posLabelBounds.bottom,
                )
                assertTrue(
                    "At ${maxWidthDp}dp ${scale}x L$ label and value must stay inline with horizontal separation",
                    balanceLabelBounds.right < balanceValueBounds.left,
                )
                assertTrue(
                    "At ${maxWidthDp}dp ${scale}x CRT must sit to the right of L$ on row 2",
                    crtLabelBounds.left > balanceValueBounds.right,
                )
                assertTrue(
                    "At ${maxWidthDp}dp ${scale}x CRT must wrap onto row 2 below LINK",
                    crtLabelBounds.top > linkLabelBounds.bottom,
                )
                assertTrue(
                    "At ${maxWidthDp}dp ${scale}x CRT value must stay within telemetry bar bounds",
                    crtValueBounds.right <= barBounds.right,
                )

                posValue.assertNoTextVisualOverflow("POS coordinate 255,255,4096 at ${maxWidthDp}dp ${scale}x font scale")
                balanceValue.assertNoTextVisualOverflow("L$ balance 42,500 at ${maxWidthDp}dp ${scale}x font scale")
                crtValue.assertNoTextVisualOverflow("CRT value $crtOnText at ${maxWidthDp}dp ${scale}x font scale")
            }
        } finally {
            app.host.setPresenceStatus(PresenceStatus.ONLINE)
            setSessionFlow(app.host.session, "_simTelemetry", SimTelemetry())
            setSessionFlow<Vec3?>(app.host.session, "_agentPosition", null)
            RuntimeEnvironment.setQualifiers("en-w411dp-h891dp")
        }
    }

    private fun SemanticsNodeInteraction.assertNoTextVisualOverflow(description: String) {
        val node = fetchSemanticsNode("Expected text node for $description")
        val action = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)
            ?: error("Node for $description does not expose SemanticsActions.GetTextLayoutResult")
        val results = mutableListOf<TextLayoutResult>()
        val succeeded = action.action?.invoke(results) == true
        assertTrue("GetTextLayoutResult action must succeed for $description", succeeded)
        assertTrue("Expected at least one TextLayoutResult for $description", results.isNotEmpty())
        results.forEachIndexed { index, result ->
            assertFalse(
                "$description must not have visual overflow (result #$index, didOverflowWidth=${result.didOverflowWidth}, didOverflowHeight=${result.didOverflowHeight})",
                result.hasVisualOverflow,
            )
        }
    }
}
