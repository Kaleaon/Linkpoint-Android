package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalDecorativeMotionAllowed
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocalReduceMotionPreference
import app.linkpoint.viewer.ui.components.SkinSlider
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCheckbox
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedRadioRow
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedSwitch
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.TimeZone

object SwissVisualSnapshotSpec : DefaultRoborazziVisualSnapshotSpec(
    suiteClassName = "SwissVisualSnapshotTest",
    testMethodNames = listOf(
        "compactLandscape640dpSwissRailDark",
        "compactLandscape640dpSwissRailDarkHighContrast",
        "compactLandscape640dpSwissRailLight",
        "compactPhone360dpSwissBottomSheetOverlayDark",
        "compactPhone360dpSwissDialogOverlayLight",
        "compactPhone360dpSwissLoginScreenLight",
        "compactPhone360dpSwissMoreScreenDark",
        "compactPhone360dpSwissNativeControlsLight",
        "compactPhone360dpSwissNativeControlsLightHighContrast",
        "compactPhone360dpSwissNoticesScreenLight",
        "compactPhone360dpSwissShellDark",
        "compactPhone360dpSwissShellLight",
        "compactPhone360dpSwissShellLightHighContrast",
        "tablet1024dpSwissWideRailDark",
        "tablet1024dpSwissWideRailLight",
    ),
)

/**
 * Deterministic Roborazzi visual snapshot tests for Swiss Grid ([LayoutPacks.SWISS])
 * covering [SwissGridShell] across compact phone (`w360dp-h800dp`), compact landscape rail
 * (`w640dp-h360dp-land`), and wide tablet (`w1024dp-h768dp-land`) in light and dark palettes,
 * [LoginScreen] with `SWISS_GRID_RULE` header and `CardStyle.RULE` cards, [MoreScreen],
 * [NoticesScreen], [ThemedSegmentedSubViewBar] (`SegStyle.TEXT`), Swiss native controls
 * (`SWISS_HAIRLINE`, `SWISS_SQUARE`, `SWISS_BAR`), and flat `0.dp` overlays
 * ([ThemedDialog] and [ThemedBottomSheet]).
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35, pinned `1.0f` font
 *   scale, UTC timezone, and native graphics (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses a 1% perceptual diff threshold (`changeThreshold = 0.01f`) matching
 *   [MetroVisualSnapshotTest], [PressVisualSnapshotTest], and [WinampVisualSnapshotTest].
 *
 * Local commands:
 * - Record / update ONLY Swiss Grid golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*SwissVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*SwissVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SwissVisualSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    private val swissPack by lazy { LayoutPacks.SWISS }
    private val darkPalette by lazy { Palettes.ALL.first { !it.light } }
    private val lightPalette by lazy { Palettes.ALL.first { it.light } }
    private lateinit var previousTimeZone: TimeZone

    @Before
    fun pinUtcTimeZone() {
        previousTimeZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After
    fun restoreTimeZone() {
        TimeZone.setDefault(previousTimeZone)
    }

    private fun advanceDeterministicFrames(
        frameCount: Int = 4,
        settleTimeMs: Long = 0L,
    ) {
        if (settleTimeMs > 0L) {
            composeRule.mainClock.advanceTimeBy(settleTimeMs)
        }
        repeat(frameCount) {
            ShadowLooper.idleMainLooper()
            Snapshot.sendApplyNotifications()
            composeRule.mainClock.advanceTimeByFrame()
        }
    }

    private fun captureRootSnapshot(
        frameCount: Int = 4,
        settleTimeMs: Long = 0L,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = SwissVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
        )
    }

    private fun captureDialogOrRootSnapshot(
        frameCount: Int = 6,
        settleTimeMs: Long = 300L,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = SwissVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            useDialogRootIfPresent = true,
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(
        session: ViewerSession,
        fieldName: String,
        value: T,
    ) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        (field.get(session) as MutableStateFlow<T>).value = value
    }

    private fun seedDeterministicSessionHost(host: ViewerHost) {
        host.networkMonitor.setOnlineStatus(true)
        host.setPrivacyShieldManualEnabled(false)
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val scope = host.activeAccountKey()
        val outboxItem = (
            host.offlineOutboxStore.enqueueNotecardDraft(
                scope,
                "Grid Index Note",
                "",
                "Meet at Ahern Welcome Plaza",
            ) as OfflineOutboxResult.Ok
            ).value
        host.pendingOutboxItems.value = listOf(outboxItem)

        setSessionFlow(
            host.session,
            "_region",
            RegionInfo(
                name = "Ahern",
                access = 13,
                handle = 1099511628032000L,
            ),
        )
        setSessionFlow(host.session, "_balance", 2450)
        setSessionFlow(host.session, "_unreadNoticeCount", 3)
        setSessionFlow(
            host.session,
            "_notifications",
            listOf(
                NotificationRecord(
                    id = "swiss-n-1",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Region maintenance",
                    body = "Ahern rolling restart scheduled at 04:00 UTC.",
                    timestampMs = 1_700_000_000_001L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = "swiss-n-2",
                    category = NotificationCategory.ACTIONABLE,
                    kind = NotificationKind.GROUP_NOTICE,
                    title = "Architecture guild",
                    body = "Swiss grid critique starts in 15 minutes.",
                    timestampMs = 1_700_000_000_002L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = "swiss-n-3",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Parcel audio",
                    body = "Stream connected at 128 kbps stereo.",
                    timestampMs = 1_700_000_000_003L,
                    status = NotificationStatus.READ,
                ),
            ),
        )
    }

    @Composable
    private fun SwissThemeFixture(
        light: Boolean,
        highContrast: Boolean = false,
        content: @Composable () -> Unit,
    ) {
        val palette = if (light) lightPalette else darkPalette
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = 1.0f),
            LocalDecorativeMotionAllowed provides false,
            LocalReduceMotionPreference provides true,
        ) {
            LinkpointTheme(
                palette = palette,
                layout = swissPack,
                highContrastOverride = highContrast,
            ) {
                content()
            }
        }
    }

    @Composable
    private fun SwissShellFixture(
        host: ViewerHost,
        isWide: Boolean,
        isCompactHeight: Boolean,
        light: Boolean,
        selected: NavDestination,
        highContrast: Boolean = false,
        title: String = "Ahern",
        subtitle: String = "Ahern · 128,128",
        balance: String = "L$2,450",
        content: @Composable () -> Unit,
    ) {
        SwissThemeFixture(light = light, highContrast = highContrast) {
            val state = ShellChromeState(
                title = title,
                subtitle = subtitle,
                balance = balance,
                isWide = isWide,
                isCompactHeight = isCompactHeight,
                snack = remember { SnackbarHostState() },
                host = host,
                destinationBadges = mapOf(NavDestination.CHAT to 3),
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = selected,
                onSelectDestination = {},
                layout = LocalLinkpointLayout.current,
                look = LocalLinkpointLook.current,
            )
            SwissGridShell(
                state = state,
                content = content,
            )
        }
    }

    @Composable
    private fun SwissShellSampleContent(
        heading: String,
        body: String,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ThemedToolPanel(
                title = heading,
                subtitle = "Ahern · 128, 128 · 0.dp Rule Grid",
                onClose = {},
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSwissShellDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.networkMonitor.setOnlineStatus(true)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SwissShellFixture(
                host = host,
                isWide = false,
                isCompactHeight = false,
                light = false,
                selected = NavDestination.WORLD,
            ) {
                SwissShellSampleContent(
                    heading = "Swiss Grid Viewport",
                    body = "Compact phone chrome with 0.dp corners, 1.dp hairline rules, and grotesque typography.",
                )
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSwissShellLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.networkMonitor.setOnlineStatus(true)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SwissShellFixture(
                host = host,
                isWide = false,
                isCompactHeight = false,
                light = true,
                selected = NavDestination.WORLD,
            ) {
                SwissShellSampleContent(
                    heading = "Swiss Grid Viewport",
                    body = "Compact phone chrome in light palette with high-contrast 1.dp rules and flat tabs.",
                )
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640dpSwissRailDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.networkMonitor.setOnlineStatus(true)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SwissShellFixture(
                host = host,
                isWide = false,
                isCompactHeight = true,
                light = false,
                selected = NavDestination.CHAT,
                title = "Chat",
            ) {
                SwissShellSampleContent(
                    heading = "Compact Landscape Rail",
                    body = "Compact-height landscape promotes the Swiss start rail and collapses header chrome.",
                )
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640dpSwissRailLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.networkMonitor.setOnlineStatus(true)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SwissShellFixture(
                host = host,
                isWide = false,
                isCompactHeight = true,
                light = true,
                selected = NavDestination.CHAT,
                title = "Chat",
            ) {
                SwissShellSampleContent(
                    heading = "Compact Landscape Rail",
                    body = "Compact-height landscape rail in light palette with crisp 1.dp dividers.",
                )
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpSwissWideRailDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.networkMonitor.setOnlineStatus(true)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SwissShellFixture(
                host = host,
                isWide = true,
                isCompactHeight = false,
                light = false,
                selected = NavDestination.INVENTORY,
                title = "Inventory",
            ) {
                SwissShellSampleContent(
                    heading = "Wide Tablet Grid",
                    body = "Persistent Swiss left rail with stacked LINK/POINT wordmark and hairline structure.",
                )
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpSwissWideRailLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.networkMonitor.setOnlineStatus(true)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SwissShellFixture(
                host = host,
                isWide = true,
                isCompactHeight = false,
                light = true,
                selected = NavDestination.INVENTORY,
                title = "Inventory",
            ) {
                SwissShellSampleContent(
                    heading = "Wide Tablet Grid",
                    body = "Persistent Swiss left rail in light palette with strict 0.dp geometry.",
                )
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSwissLoginScreenLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.networkMonitor.setOnlineStatus(true)
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        host.setLayout(swissPack.key)
        host.setPalette(lightPalette.key)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SwissThemeFixture(light = true) {
                LoginScreen(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSwissMoreScreenDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicSessionHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SwissThemeFixture(light = false) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    MoreScreen(host = host)
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSwissNoticesScreenLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicSessionHost(host)
        val noticeSubViews = listOf(
            SubViewEntry(id = "system", label = "System", shortLabel = "SYS"),
            SubViewEntry(id = "im", label = "Messages", shortLabel = "IM"),
            SubViewEntry(id = "archive", label = "Archive", shortLabel = "ARC"),
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SwissShellFixture(
                host = host,
                isWide = false,
                isCompactHeight = false,
                light = true,
                selected = NavDestination.MORE,
                title = "Notices",
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    ThemedSegmentedSubViewBar(
                        entries = noticeSubViews,
                        selectedId = "system",
                        onSelect = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                    NoticesScreen(host = host)
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSwissNativeControlsLight() {
        val subViews = listOf(
            SubViewEntry(id = "grid", label = "Grid", shortLabel = "GRID"),
            SubViewEntry(id = "type", label = "Typography", shortLabel = "TYPE"),
            SubViewEntry(id = "rules", label = "Rules", shortLabel = "RULE"),
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SwissThemeFixture(light = true) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ThemedSegmentedSubViewBar(
                        entries = subViews,
                        selectedId = "grid",
                        onSelect = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ThemedToolPanel(
                        title = "Swiss Native Controls",
                        subtitle = "SWISS_HAIRLINE · SWISS_SQUARE · SWISS_BAR",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ThemedSwitch(checked = true, onCheckedChange = {})
                                ThemedSwitch(checked = false, onCheckedChange = {})
                                ThemedCheckbox(checked = true, onCheckedChange = {})
                                ThemedCheckbox(checked = false, onCheckedChange = {})
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .selectableGroup(),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                ThemedRadioRow(
                                    title = "Strict 16.dp baseline grid",
                                    selected = true,
                                    onClick = {},
                                )
                                ThemedRadioRow(
                                    title = "Compact 8.dp modular grid",
                                    selected = false,
                                    onClick = {},
                                )
                            }
                            SkinSlider(
                                value = 0.65f,
                                onValueChange = {},
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSwissDialogOverlayLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SwissThemeFixture(light = true) {
                ThemedDialog(
                    title = "Parcel Permissions",
                    subtitle = "Ahern Welcome Plaza · 0.dp Flat Modal",
                    onDismissRequest = {},
                    playTransitionSound = false,
                    dismissButton = {
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.OUTLINED,
                            playInteractionSound = false,
                        ) {
                            Text("Cancel")
                        }
                    },
                    confirmButton = {
                        ThemedButton(
                            onClick = {},
                            variant = ThemedButtonVariant.PRIMARY,
                            playInteractionSound = false,
                        ) {
                            Text("Apply")
                        }
                    },
                ) {
                    Text(
                        text = "Allow group members to rez objects and run scripts on this parcel.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        captureDialogOrRootSnapshot(settleTimeMs = 300L)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSwissBottomSheetOverlayDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SwissThemeFixture(light = false) {
                val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ThemedBottomSheet(
                        onDismissRequest = {},
                        title = "Region Telemetry",
                        subtitle = "Ahern · 0.dp Flat Sheet",
                        sheetState = sheetState,
                        playTransitionSound = false,
                        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                text = "Simulator dilation: 1.00 · Script time: 3.4 ms",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Swiss Grid bottom sheet renders with strict 0.dp top corners and hairline rule framing.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
        captureDialogOrRootSnapshot(settleTimeMs = 1000L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSwissShellLightHighContrast() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.networkMonitor.setOnlineStatus(true)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SwissShellFixture(
                host = host,
                isWide = false,
                isCompactHeight = false,
                light = true,
                selected = NavDestination.WORLD,
                highContrast = true,
            ) {
                SwissShellSampleContent(
                    heading = "Swiss Grid High Contrast",
                    body = "Compact phone chrome in High Contrast with 2.dp structural rules and 3.dp active indicator.",
                )
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun compactLandscape640dpSwissRailDarkHighContrast() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.networkMonitor.setOnlineStatus(true)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SwissShellFixture(
                host = host,
                isWide = false,
                isCompactHeight = true,
                light = false,
                selected = NavDestination.CHAT,
                highContrast = true,
                title = "Chat",
            ) {
                SwissShellSampleContent(
                    heading = "Compact Landscape High Contrast",
                    body = "Compact-height landscape rail with 2.dp High Contrast dividers and preserved vertical budget.",
                )
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpSwissNativeControlsLightHighContrast() {
        val subViews = listOf(
            SubViewEntry(id = "grid", label = "Grid", shortLabel = "GRID"),
            SubViewEntry(id = "type", label = "Typography", shortLabel = "TYPE"),
            SubViewEntry(id = "rules", label = "Rules", shortLabel = "RULE"),
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            SwissThemeFixture(light = true, highContrast = true) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    ThemedSegmentedSubViewBar(
                        entries = subViews,
                        selectedId = "grid",
                        onSelect = {},
                        modifier = Modifier.fillMaxWidth(),
                    )
                    ThemedToolPanel(
                        title = "Swiss Native Controls (HC)",
                        subtitle = "2.dp HAIRLINE · 3.dp ACTIVE UNDERLINE",
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ThemedSwitch(checked = true, onCheckedChange = {})
                                ThemedSwitch(checked = false, onCheckedChange = {})
                                ThemedCheckbox(checked = true, onCheckedChange = {})
                                ThemedCheckbox(checked = false, onCheckedChange = {})
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .selectableGroup(),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                ThemedRadioRow(
                                    title = "Strict 16.dp baseline grid",
                                    selected = true,
                                    onClick = {},
                                )
                                ThemedRadioRow(
                                    title = "Compact 8.dp modular grid",
                                    selected = false,
                                    onClick = {},
                                )
                            }
                            SkinSlider(
                                value = 0.65f,
                                onValueChange = {},
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                }
            }
        }
        captureRootSnapshot()
    }
}
