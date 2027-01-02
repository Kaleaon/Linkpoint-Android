package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.Palettes
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class ParcelStatusCoordinateScopingRobolectricTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    private fun testHost() = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host

    @Suppress("UNCHECKED_CAST")
    private fun <T> sessionFlow(
        session: ViewerSession,
        fieldName: String,
    ): MutableStateFlow<T> {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        return field.get(session) as MutableStateFlow<T>
    }

    private fun sampleRegion(name: String = "Ahern") = RegionInfo(
        name = name,
        access = 21,
        handle = 1099511628032000L,
    )

    private fun sampleParcel(name: String = "Ahern Welcome Plaza") = ParcelInfo(
        localId = 1,
        name = name,
        description = "",
        areaSqm = 1024,
        ownerId = null,
        maxPrims = 300,
        totalPrims = 50,
        musicUrl = "",
        mediaUrl = "",
        parcelFlags = ParcelFlags.ALLOW_FLY,
    )

    @After
    fun tearDown() {
        val host = testHost()
        val _ = host.layoutPackController.setZen(false)
        sessionFlow<Vec3?>(host.session, "_agentPosition").value = null
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun mainChromeModeHasZeroRecompositionsAcrossFiftyPositionUpdatesWhenSheetClosed() {
        val host = testHost()
        val _ = host.layoutPackController.setZen(false)
        sessionFlow<ConnectionState>(host.session, "_state").value = ConnectionState.CONNECTED
        sessionFlow<RegionInfo?>(host.session, "_region").value = sampleRegion()
        sessionFlow<ParcelInfo?>(host.session, "_parcel").value = sampleParcel()
        val positionFlow = sessionFlow<Vec3?>(host.session, "_agentPosition")
        positionFlow.value = Vec3(128.0f, 128.0f, 24.0f)
        composeRule.waitForIdle()
        val baselineSubscriptions = positionFlow.subscriptionCount.value

        val mainRecompositions = AtomicInteger(0)
        val chromeHostRecompositions = AtomicInteger(0)
        val topOverlayRecompositions = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                CompositionLocalProvider(
                    LocalRecompositionObserver provides { tag ->
                        when (tag) {
                            "Main" -> mainRecompositions.incrementAndGet()
                            "RootMainChromeShellHost" -> chromeHostRecompositions.incrementAndGet()
                            "RootMainTopOverlayHost" -> topOverlayRecompositions.incrementAndGet()
                        }
                    },
                ) {
                    Main(
                        host = host,
                        state = ConnectionState.CONNECTED,
                        worldViewportOverride = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val baselineMain = mainRecompositions.get()
        val baselineChrome = chromeHostRecompositions.get()
        val baselineTopOverlay = topOverlayRecompositions.get()
        assertTrue("Expected initial composition of Main", baselineMain >= 1)
        assertTrue("Expected initial composition of RootMainChromeShellHost", baselineChrome >= 1)
        assertTrue("Expected initial composition of RootMainTopOverlayHost", baselineTopOverlay >= 1)
        assertEquals(
            "Main must not subscribe to agentPosition while ParcelStatusQuickSheet is closed",
            baselineSubscriptions,
            positionFlow.subscriptionCount.value,
        )

        for (i in 1..50) {
            positionFlow.value = Vec3(128.0f + i * 0.15f, 128.0f + i * 0.25f, 24.0f + i * 0.10f)
            composeRule.waitForIdle()
        }

        assertEquals(
            "Main must not recompose on agentPosition emissions when sheet is closed",
            baselineMain,
            mainRecompositions.get(),
        )
        assertEquals(
            "RootMainChromeShellHost must not recompose on agentPosition emissions when sheet is closed",
            baselineChrome,
            chromeHostRecompositions.get(),
        )
        assertEquals(
            "RootMainTopOverlayHost must not recompose on agentPosition emissions when sheet is closed",
            baselineTopOverlay,
            topOverlayRecompositions.get(),
        )
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun mainZenModeHasZeroRecompositionsAcrossFiftyPositionUpdates() {
        val host = testHost()
        val _ = host.layoutPackController.setZen(true)
        sessionFlow<ConnectionState>(host.session, "_state").value = ConnectionState.CONNECTED
        sessionFlow<RegionInfo?>(host.session, "_region").value = sampleRegion()
        sessionFlow<ParcelInfo?>(host.session, "_parcel").value = sampleParcel()
        val positionFlow = sessionFlow<Vec3?>(host.session, "_agentPosition")
        positionFlow.value = Vec3(64.0f, 96.0f, 25.0f)
        composeRule.waitForIdle()
        val baselineSubscriptions = positionFlow.subscriptionCount.value

        val mainRecompositions = AtomicInteger(0)
        val zenHostRecompositions = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                CompositionLocalProvider(
                    LocalRecompositionObserver provides { tag ->
                        when (tag) {
                            "Main" -> mainRecompositions.incrementAndGet()
                            "RootMainZenShellHost" -> zenHostRecompositions.incrementAndGet()
                        }
                    },
                ) {
                    Main(
                        host = host,
                        state = ConnectionState.CONNECTED,
                        worldViewportOverride = { _, _, _, _ ->
                            Box(Modifier.fillMaxSize().testTag("stub_world_viewport"))
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        if (zenHostRecompositions.get() == 0) {
            val _ = composeRule.onNodeWithTag("nav_tab_world").performClick()
            composeRule.waitForIdle()
        }

        val baselineMain = mainRecompositions.get()
        val baselineZen = zenHostRecompositions.get()
        assertTrue("Expected initial composition of Main in Zen Mode", baselineMain >= 1)
        assertTrue("Expected initial composition of RootMainZenShellHost", baselineZen >= 1)
        assertEquals(
            "Zen Mode must not subscribe to agentPosition",
            baselineSubscriptions,
            positionFlow.subscriptionCount.value,
        )

        for (i in 1..50) {
            positionFlow.value = Vec3(64.0f + i * 0.2f, 96.0f + i * 0.3f, 25.0f + i * 0.1f)
            composeRule.waitForIdle()
        }

        assertEquals(
            "Main must not recompose on agentPosition emissions in Zen Mode",
            baselineMain,
            mainRecompositions.get(),
        )
        assertEquals(
            "RootMainZenShellHost must not recompose on agentPosition emissions in Zen Mode",
            baselineZen,
            zenHostRecompositions.get(),
        )
    }

    @Test
    fun parcelStatusQuickSheetQuantizesToRoundedIntegerCoordinatesWhenOpen() {
        val host = testHost()
        val positionFlow = sessionFlow<Vec3?>(host.session, "_agentPosition")
        positionFlow.value = Vec3(128.2f, 127.8f, 24.4f)
        composeRule.waitForIdle()
        val baselineSubscriptions = positionFlow.subscriptionCount.value
        val baseSnapshot = ParcelStatusSnapshot.from(
            region = sampleRegion(),
            parcel = sampleParcel(),
            agentPosition = null,
            hideLocation = false,
            isConnected = true,
        )

        val sheetRecompositions = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                CompositionLocalProvider(
                    LocalRecompositionObserver provides { tag ->
                        if (tag == "ParcelStatusQuickSheet") sheetRecompositions.incrementAndGet()
                    },
                ) {
                    val snack = remember { SnackbarHostState() }
                    RootMainGlobalModalOverlays(
                        host = host,
                        snack = snack,
                        isInPictureInPictureMode = false,
                        destination = NavDestination.WORLD,
                        showAppearanceSheet = false,
                        showBalanceDialog = false,
                        showParcelStatusSheet = true,
                        parcelStatus = baseSnapshot,
                        abuseReportTarget = null,
                        inventoryShareTarget = null,
                        onDismissAppearanceSheet = {},
                        onDismissBalanceDialog = {},
                        onDismissParcelStatusSheet = {},
                        onSelectDestination = {},
                        onOpenSettingsDestination = { _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_status_sheet_subtitle")
            .assertIsDisplayed()
            .assertTextEquals("Ahern (128, 128, 24)")
        assertEquals(
            "Open ParcelStatusQuickSheet with visible location should attach one agentPosition collector",
            baselineSubscriptions + 1,
            positionFlow.subscriptionCount.value,
        )

        val baselineSheet = sheetRecompositions.get()
        assertTrue("Expected initial composition of ParcelStatusQuickSheet", baselineSheet >= 1)

        // Sub-meter movements that remain within the same roundToInt() bucket must not recompose the sheet.
        positionFlow.value = Vec3(128.4f, 127.6f, 24.1f)
        composeRule.waitForIdle()
        positionFlow.value = Vec3(127.51f, 128.49f, 23.51f)
        composeRule.waitForIdle()

        assertEquals(
            "ParcelStatusQuickSheet must ignore sub-meter updates within the same rounded integer",
            baselineSheet,
            sheetRecompositions.get(),
        )
        val _ = composeRule.onNodeWithTag("parcel_status_sheet_subtitle")
            .assertTextEquals("Ahern (128, 128, 24)")

        // Crossing a rounded integer boundary updates the sheet subtitle.
        positionFlow.value = Vec3(128.6f, 127.4f, 24.6f)
        composeRule.waitForIdle()

        val _ = composeRule.onNodeWithTag("parcel_status_sheet_subtitle")
            .assertTextEquals("Ahern (129, 127, 25)")
        assertTrue(
            "ParcelStatusQuickSheet should recompose when crossing a rounded integer meter boundary",
            sheetRecompositions.get() > baselineSheet,
        )
    }

    @Test
    fun parcelStatusQuickSheetSkipsPositionCollectionWhenHideLocationIsTrue() {
        val host = testHost()
        val positionFlow = sessionFlow<Vec3?>(host.session, "_agentPosition")
        positionFlow.value = Vec3(128.2f, 127.8f, 24.4f)
        composeRule.waitForIdle()
        val baselineSubscriptions = positionFlow.subscriptionCount.value
        val hiddenSnapshot = ParcelStatusSnapshot.from(
            region = sampleRegion(),
            parcel = sampleParcel(),
            agentPosition = null,
            hideLocation = true,
            isConnected = true,
        )

        val sheetRecompositions = AtomicInteger(0)

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                CompositionLocalProvider(
                    LocalRecompositionObserver provides { tag ->
                        if (tag == "ParcelStatusQuickSheet") sheetRecompositions.incrementAndGet()
                    },
                ) {
                    val snack = remember { SnackbarHostState() }
                    RootMainGlobalModalOverlays(
                        host = host,
                        snack = snack,
                        isInPictureInPictureMode = false,
                        destination = NavDestination.WORLD,
                        showAppearanceSheet = false,
                        showBalanceDialog = false,
                        showParcelStatusSheet = true,
                        parcelStatus = hiddenSnapshot,
                        abuseReportTarget = null,
                        inventoryShareTarget = null,
                        onDismissAppearanceSheet = {},
                        onDismissBalanceDialog = {},
                        onDismissParcelStatusSheet = {},
                        onSelectDestination = {},
                        onOpenSettingsDestination = { _, _ -> },
                    )
                }
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("parcel_status_sheet_subtitle").assertDoesNotExist()
        val _ = composeRule.onNodeWithTag("parcel_status_action_copy_slurl").assertIsNotEnabled()
        assertEquals(
            "hideLocation=true must skip agentPosition collection via flowOf(null)",
            baselineSubscriptions,
            positionFlow.subscriptionCount.value,
        )

        val baselineSheet = sheetRecompositions.get()
        for (i in 1..10) {
            positionFlow.value = Vec3(130.0f + i, 140.0f + i, 30.0f + i)
            composeRule.waitForIdle()
        }

        assertEquals(
            "ParcelStatusQuickSheet must not recompose on agentPosition updates when hideLocation is true",
            baselineSheet,
            sheetRecompositions.get(),
        )
        assertEquals(baselineSubscriptions, positionFlow.subscriptionCount.value)
    }

    @Test
    fun pictureInPictureSkipsParcelStatusSheetAndPositionCollection() {
        val host = testHost()
        val positionFlow = sessionFlow<Vec3?>(host.session, "_agentPosition")
        positionFlow.value = Vec3(128.2f, 127.8f, 24.4f)
        composeRule.waitForIdle()
        val baselineSubscriptions = positionFlow.subscriptionCount.value
        val baseSnapshot = ParcelStatusSnapshot.from(
            region = sampleRegion(),
            parcel = sampleParcel(),
            agentPosition = null,
            hideLocation = false,
            isConnected = true,
        )

        composeRule.setContent {
            LinkpointTheme(
                palette = Palettes.ALL.first(),
                layout = LayoutPacks.DEFAULT,
            ) {
                val snack = remember { SnackbarHostState() }
                RootMainGlobalModalOverlays(
                    host = host,
                    snack = snack,
                    isInPictureInPictureMode = true,
                    destination = NavDestination.WORLD,
                    showAppearanceSheet = false,
                    showBalanceDialog = false,
                    showParcelStatusSheet = true,
                    parcelStatus = baseSnapshot,
                    abuseReportTarget = null,
                    inventoryShareTarget = null,
                    onDismissAppearanceSheet = {},
                    onDismissBalanceDialog = {},
                    onDismissParcelStatusSheet = {},
                    onSelectDestination = {},
                    onOpenSettingsDestination = { _, _ -> },
                )
            }
        }
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("parcel_status_quick_sheet").assertDoesNotExist()
        assertEquals(
            "Picture-in-Picture mode must not subscribe to agentPosition",
            baselineSubscriptions,
            positionFlow.subscriptionCount.value,
        )
    }
}
