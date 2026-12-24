package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.NotificationCategory
import app.linkpoint.core.model.NotificationKind
import app.linkpoint.core.model.NotificationRecord
import app.linkpoint.core.model.NotificationStatus
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.tools.ContactSet
import app.linkpoint.core.tools.ResolvedContactSetInfo
import app.linkpoint.viewer.KeywordAlertConfig
import app.linkpoint.viewer.KeywordAlertMatcher
import app.linkpoint.viewer.KeywordAlertScope
import app.linkpoint.viewer.R
import app.linkpoint.viewer.SubViewEntry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.layout.LpRect
import app.linkpoint.viewer.layout.LpViewport
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedHudSurface
import app.linkpoint.viewer.ui.components.ThemedSegmentedSubViewBar
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.world.FakeWorldRenderEngine
import app.linkpoint.viewer.world.RenderBackendStatus
import com.github.takahirom.roborazzi.RoborazziOptions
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
import java.util.UUID

object MetroVisualSnapshotSpec : DefaultRoborazziVisualSnapshotSpec(
    suiteClassName = "MetroVisualSnapshotTest",
    testMethodNames = listOf(
        "compactPhone360dpMetroChatTranscriptDark",
        "compactPhone360dpMetroDropdownOverlayDark",
        "compactPhone360dpMetroDropdownOverlayLight",
        "compactPhone360dpMetroMoreLiveTilesDark",
        "compactPhone360dpMetroOverlaysDark",
        "compactPhone360dpMetroOverlaysLight",
        "compactPhone360dpMetroPivotSubViewDark",
        "compactPhone360dpMetroShellWorldDark",
        "compactPhone360dpMetroShellWorldLight",
        "compactPhone360dpMetroWorldHudDark",
        "tablet1024dpMetroDesktopChromeDark",
        "tablet1024dpMetroDesktopChromeLight",
        "tablet1024dpMetroDesktopWorkspaceDark",
        "tablet1024dpMetroDesktopWorkspaceFrutigerAeroPalette",
        "tablet1024dpMetroTwoPaneSplitDark",
        "tablet1024dpMetroWideRailAndLiveTilesDark",
        "tablet1024dpMetroWideRailAndLiveTilesLight",
    ),
)

/**
 * Deterministic Roborazzi visual snapshot tests for Metro ([LayoutPacks.METRO] /
 * [NavChrome.TOP_PIVOT]) across compact phone (`w360dp-h800dp`) and wide tablet
 * (`w1024dp-h768dp-land`) form factors, covering the 96 dp compact shell chrome,
 * [MoreScreen] Live Tiles, [ThemedSegmentedSubViewBar], live World HUD overlays
 * ([WorldHudTopOverlay] and [WorldCamFlyActionCluster] via [WorldScreenHudTestHost]),
 * live chat transcripts ([TranscriptList]), wide text-only rail, tablet two-pane split
 * ([NonWorldSplitHost]), desktop-mode chrome ([DesktopWorkspaceShell], [DesktopMenuBar],
 * [DesktopTaskbar], [FloaterWindowFrame], and [DesktopCameraHud]), and overlay surfaces
 * ([ThemedToolPanel], [ThemedHudSurface], [ThemedDropdownMenu], and [LinkpointSnackbarHost]) in
 * dark and light palettes.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35, pinned `1.0f` font
 *   scale, UTC timezone, and native graphics (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses a strict 0.2% perceptual diff threshold (`changeThreshold = 0.002f`) so small header,
 *   subtitle, typography, and `3.dp x 20.dp` `section_title_metro_bar` regressions fail
 *   verification on both compact phone (`360x800dp`) and tablet (`1024x768dp`) canvases.
 *   Animated or popup surfaces may define a separate per-surface [RoborazziOptions] constant
 *   only if required.
 *
 * Local commands:
 * - Record / update ONLY Metro golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*MetroVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*MetroVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MetroVisualSnapshotTest {

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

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
        val configName = MetroVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            roborazziOptions = SNAPSHOT_OPTIONS,
        )
    }

    private fun capturePopupSnapshot(
        frameCount: Int = 6,
        settleTimeMs: Long = 300L,
    ) {
        advanceDeterministicFrames(frameCount = frameCount, settleTimeMs = settleTimeMs)
        val configName = MetroVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            targetNode = composeRule.onNode(isPopup()),
            invariantRootNode = composeRule.onNode(isPopup(), useUnmergedTree = true).fetchSemanticsNode(),
            roborazziOptions = SNAPSHOT_OPTIONS,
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

    private fun seedDeterministicLiveTilesHost(host: ViewerHost) {
        host.networkMonitor.setOnlineStatus(true)
        host.setPrivacyShieldManualEnabled(false)
        host.prefs.gridKey = Grid.AGNI.key
        host.prefs.rememberedName = "Alice Resident"
        val scope = host.activeAccountKey()
        val outboxItem = (
            host.offlineOutboxStore.enqueueNotecardDraft(
                scope,
                "Trip Note",
                "",
                "See you in world",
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
        setSessionFlow(host.session, "_unreadNoticeCount", 4)
        setSessionFlow(
            host.session,
            "_notifications",
            listOf(
                NotificationRecord(
                    id = "n-1",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "Region notice",
                    body = "Restarting soon",
                    timestampMs = 1_700_000_000_001L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = "n-2",
                    category = NotificationCategory.ACTIONABLE,
                    kind = NotificationKind.GROUP_NOTICE,
                    title = "Builder meetup",
                    body = "Tonight",
                    timestampMs = 1_700_000_000_002L,
                    status = NotificationStatus.UNREAD,
                ),
                NotificationRecord(
                    id = "n-3",
                    category = NotificationCategory.ALERTS,
                    kind = NotificationKind.SIMULATOR_ALERT,
                    title = "System status",
                    body = "All green",
                    timestampMs = 1_700_000_000_003L,
                    status = NotificationStatus.UNREAD,
                ),
            ),
        )
    }

    @Composable
    private fun MetroThemeFixture(
        light: Boolean,
        content: @Composable () -> Unit,
    ) {
        val palette = if (light) lightPalette else darkPalette
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = 1.0f),
        ) {
            LinkpointTheme(palette = palette, layout = LayoutPacks.METRO) {
                content()
            }
        }
    }

    @Composable
    private fun MetroShellFixture(
        host: ViewerHost,
        isWide: Boolean,
        light: Boolean,
        selected: NavDestination,
        title: String = "Welcome Island",
        subtitle: String = "Welcome Island · 128,128",
        balance: String = "L$1,250",
        content: @Composable () -> Unit,
    ) {
        MetroThemeFixture(light = light) {
            val state = ShellChromeState(
                title = title,
                subtitle = subtitle,
                balance = balance,
                isWide = isWide,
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
            LinkpointNavChromeShell(
                navChrome = NavChrome.TOP_PIVOT,
                state = state,
                content = content,
            )
        }
    }

    @Composable
    private fun MetroOverlaysFixture(light: Boolean) {
        val snackHostState = remember { SnackbarHostState() }
        MetroThemeFixture(light = light) {
            LaunchedEffect(Unit) {
                val _ = snackHostState.showSnackbar(
                    message = "Landmark saved to Ahern favorites",
                    actionLabel = "Undo",
                    withDismissAction = true,
                    duration = SnackbarDuration.Indefinite,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(12.dp),
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ThemedToolPanel(
                        title = "Region Telemetry",
                        subtitle = "Ahern · 128, 128 · 45.0 FPS",
                        onClose = {},
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "Simulator dilation: 1.00 · Script time: 4.2 ms",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Text(
                            text = "Active avatars: 14 · Parcel audio: Connected",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    ThemedHudSurface(
                        showTopStrip = true,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                text = "METRO HUD STRIP",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "Camera: Orbit · Fly: Off · Voice: Ready",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
                LinkpointSnackbarHost(
                    hostState = snackHostState,
                    modifier = Modifier.align(Alignment.BottomCenter),
                )
            }
        }
    }

    @Composable
    private fun MetroDropdownFixture(light: Boolean) {
        MetroThemeFixture(light = light) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(16.dp),
            ) {
                Box {
                    ThemedButton(
                        onClick = {},
                        playInteractionSound = false,
                    ) {
                        Text("Region Actions")
                    }
                    ThemedDropdownMenu(
                        expanded = true,
                        onDismissRequest = {},
                    ) {
                        ThemedDropdownMenuItem(
                            text = { Text("Set Home Here") },
                            onClick = {},
                            playInteractionSound = false,
                        )
                        ThemedDropdownMenuItem(
                            text = { Text("Copy SLURL") },
                            onClick = {},
                            playInteractionSound = false,
                        )
                        ThemedDropdownMenuItem(
                            text = { Text("Region Restart Status") },
                            onClick = {},
                            playInteractionSound = false,
                        )
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroShellWorldDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.networkMonitor.setOnlineStatus(true)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroShellFixture(
                host = host,
                isWide = false,
                light = false,
                selected = NavDestination.WORLD,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "METRO // WORLD VIEWPORT",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Compact phone World view collapses header row and locks top pivot plus bottom app bar to 96 dp.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroShellWorldLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.networkMonitor.setOnlineStatus(true)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroShellFixture(
                host = host,
                isWide = false,
                light = true,
                selected = NavDestination.WORLD,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = "METRO // WORLD VIEWPORT",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "Compact phone World view collapses header row and locks top pivot plus bottom app bar to 96 dp.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroMoreLiveTilesDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroThemeFixture(light = false) {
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
    fun compactPhone360dpMetroPivotSubViewDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        host.networkMonitor.setOnlineStatus(true)
        val subViews = listOf(
            SubViewEntry(id = "local", label = "Local Chat", shortLabel = "LOCAL"),
            SubViewEntry(id = "im", label = "Instant Messages", shortLabel = "IM"),
            SubViewEntry(id = "groups", label = "Groups", shortLabel = "GRP"),
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroShellFixture(
                host = host,
                isWide = false,
                light = false,
                selected = NavDestination.CHAT,
                title = "Chat",
                subtitle = "Ahern · 128,128",
            ) {
                Column(modifier = Modifier.fillMaxSize()) {
                    ThemedSegmentedSubViewBar(
                        entries = subViews,
                        selectedId = "local",
                        onSelect = {},
                    )
                    Spacer(Modifier.height(12.dp))
                    Column(
                        modifier = Modifier.padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "LOCAL CHAT TRANSCRIPT",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "Secondary pivot tier renders flat uppercase tabs above the active conversation body.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMetroWideRailAndLiveTilesDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroShellFixture(
                host = host,
                isWide = true,
                light = false,
                selected = NavDestination.MORE,
                title = "More",
                subtitle = "Ahern · 128,128",
                balance = "L$2,450",
            ) {
                MoreScreen(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMetroWideRailAndLiveTilesLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroShellFixture(
                host = host,
                isWide = true,
                light = true,
                selected = NavDestination.MORE,
                title = "More",
                subtitle = "Ahern · 128,128",
                balance = "L$2,450",
            ) {
                MoreScreen(host = host)
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroOverlaysDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroOverlaysFixture(light = false)
        }
        captureRootSnapshot(frameCount = 6, settleTimeMs = 500L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroOverlaysLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroOverlaysFixture(light = true)
        }
        captureRootSnapshot(frameCount = 6, settleTimeMs = 500L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroDropdownOverlayDark() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroDropdownFixture(light = false)
        }
        capturePopupSnapshot(frameCount = 6, settleTimeMs = 300L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroDropdownOverlayLight() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroDropdownFixture(light = true)
        }
        capturePopupSnapshot(frameCount = 6, settleTimeMs = 300L)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroWorldHudDark() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroThemeFixture(light = false) {
                val selection = remember { FakeWorldRenderEngine() to RenderBackendStatus() }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    WorldScreenHudTestHost(
                        host = host,
                        selection = selection,
                    )
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpMetroChatTranscriptDark() {
        val contactSet = ContactSet(id = "vip", name = "VIP", colorArgb = 0xFF00A2EDL)
        val messages = listOf(
            TranscriptMessage(
                id = 201L,
                senderId = CHAT_SENDER_ID,
                senderHeader = "Alice Resident",
                actionSenderName = "Alice Resident",
                bodyText = "Region handoff to Ahern completed with clean frame pacing.",
                outgoing = false,
                timestampMs = FIXED_TIMESTAMP_MS,
                isObject = false,
                isHistorical = false,
            ),
            TranscriptMessage(
                id = 202L,
                senderId = null,
                senderHeader = "You",
                actionSenderName = "You",
                bodyText = "Copy that, meeting near the sandbox plaza in a minute.",
                outgoing = true,
                timestampMs = FIXED_TIMESTAMP_MS + 60_000L,
                isObject = false,
                isHistorical = false,
            ),
            TranscriptMessage(
                id = 203L,
                senderId = AVATAR_GUIDE_ID,
                senderHeader = "Grid Guide",
                actionSenderName = "Grid Guide",
                bodyText = "Parcel audio is online and build permissions are enabled.",
                outgoing = false,
                timestampMs = FIXED_TIMESTAMP_MS + 120_000L,
                isObject = false,
                isHistorical = false,
            ),
        )
        val matcher = KeywordAlertMatcher.compile(
            config = KeywordAlertConfig(
                enabled = true,
                rawKeywords = "Ahern",
                watchLocalChat = true,
            ),
        )
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroThemeFixture(light = false) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    TranscriptList(
                        messages = messages,
                        emptyMessage = "No messages",
                        clipboardLabel = "Chat",
                        rowTestTagPrefix = "local_chat_row_",
                        resolveContactSet = { id, _ ->
                            if (id == CHAT_SENDER_ID) {
                                ResolvedContactSetInfo(
                                    sets = listOf(contactSet),
                                    primarySet = contactSet,
                                    colorArgb = contactSet.colorArgb,
                                    alias = null,
                                )
                            } else {
                                ResolvedContactSetInfo()
                            }
                        },
                        keywordMatcher = matcher,
                        keywordScope = KeywordAlertScope.LOCAL_CHAT,
                    )
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMetroTwoPaneSplitDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroShellFixture(
                host = host,
                isWide = true,
                light = false,
                selected = NavDestination.MORE,
                title = "More",
                subtitle = "Ahern · 128,128",
                balance = "L$2,450",
            ) {
                NonWorldSplitHost(
                    host = host,
                    destination = NavDestination.MORE,
                    splitMode = SplitCockpitMode.WIDE_HORIZONTAL,
                    posture = WindowPostureState.FLAT,
                    containerOriginInWindow = Offset.Zero,
                    containerWidthPx = 1024f,
                    containerHeightPx = 768f,
                    paneMode = PersistentSidePaneMode.BOTH,
                    onCyclePaneMode = {},
                    onSelectPaneMode = {},
                ) {
                    MoreScreen(host = host)
                }
            }
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Composable
    private fun MetroDesktopChromeFixture(
        host: ViewerHost,
        light: Boolean,
    ) {
        MetroThemeFixture(light = light) {
            val desktopFloaters = listOf(
                DesktopFloaterEntry(
                    id = "chat",
                    titleRes = R.string.shell_desktop_floater_chat,
                    shortcutLabel = "Ctrl+H",
                    isOpen = true,
                    isFocused = true,
                ),
                DesktopFloaterEntry(
                    id = "inventory",
                    titleRes = R.string.shell_desktop_floater_inventory,
                    shortcutLabel = "Ctrl+I",
                    isOpen = true,
                    isFocused = false,
                ),
                DesktopFloaterEntry(
                    id = "friends",
                    titleRes = R.string.shell_desktop_floater_friends,
                    shortcutLabel = "Ctrl+P",
                    isOpen = true,
                    isMinimized = true,
                    isFocused = false,
                ),
            )
            val state = ShellChromeState(
                title = "Ahern",
                subtitle = "Ahern · 128,128",
                balance = "L$2,450",
                isWide = true,
                snack = remember { SnackbarHostState() },
                host = host,
                onOpenBalance = {},
                onOpenMyProfile = {},
                onOpenAppearance = {},
                onLogout = {},
                selectedDestination = NavDestination.WORLD,
                onSelectDestination = {},
                layout = LocalLinkpointLayout.current,
                look = LocalLinkpointLook.current,
                desktopChrome = DesktopChromeState(
                    enabled = true,
                    floaters = desktopFloaters,
                    camHudActive = true,
                    clockText = "14:30",
                ),
            )
            val viewport = LpViewport(widthDp = 1024, heightDp = 700)
            DesktopWorkspaceShell(state = state) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.background),
                ) {
                    FloaterWindowFrame(
                        panelId = "inventory",
                        title = "Inventory",
                        rect = LpRect(xDp = 24, yDp = 24, widthDp = 320, heightDp = 240),
                        viewport = viewport,
                        stackIndex = 0,
                        isFocused = false,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Clothing & Outfits",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Metro Sharp 0dp Inactive Floater",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    FloaterWindowFrame(
                        panelId = "chat",
                        title = "Nearby Chat",
                        rect = LpRect(xDp = 280, yDp = 120, widthDp = 360, heightDp = 260),
                        viewport = viewport,
                        stackIndex = 1,
                        isFocused = true,
                        shaded = false,
                        canMinimise = true,
                        canClose = true,
                        onFocus = {},
                        onRectChange = {},
                        onToggleShade = {},
                        onMinimise = {},
                        onClose = {},
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text(
                                text = "Alice Resident: Ahern sandbox is live.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "Metro Sharp 0dp Active Floater",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    DesktopCameraHud(
                        camMode = CameraMode.ORBIT,
                        onAction = {},
                        onClose = {},
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(16.dp),
                    )
                }
            }
        }
    }

    @Composable
    private fun MetroDesktopWorkspaceFixture(
        host: ViewerHost,
        palette: PaletteDef,
    ) {
        val baseDensity = LocalDensity.current
        CompositionLocalProvider(
            LocalDensity provides Density(density = baseDensity.density, fontScale = 1.0f),
        ) {
            LinkpointTheme(palette = palette, layout = LayoutPacks.METRO) {
                val floaters = defaultDesktopFloaters().map { entry ->
                    when (entry.id) {
                        "chat" -> entry.copy(isOpen = true, isFocused = true)
                        "inventory" -> entry.copy(isOpen = true, isFocused = false)
                        else -> entry
                    }
                }
                val state = ShellChromeState(
                    title = "Ahern",
                    subtitle = "Ahern · 128,128",
                    balance = "L$2,450",
                    isWide = true,
                    snack = remember { SnackbarHostState() },
                    host = host,
                    onOpenBalance = {},
                    onOpenMyProfile = {},
                    onOpenAppearance = {},
                    onLogout = {},
                    selectedDestination = NavDestination.WORLD,
                    onSelectDestination = {},
                    layout = LocalLinkpointLayout.current,
                    look = LocalLinkpointLook.current,
                    telemetry = ShellTelemetrySummary(
                        fps = 60,
                        simStatus = "SIM OK",
                        regionName = "Ahern",
                        regionMaturity = "G",
                        connectionState = ConnectionState.CONNECTED,
                    ),
                    desktopChrome = DesktopChromeState(
                        enabled = true,
                        floaters = floaters,
                        camHudActive = true,
                        clockText = "14:25",
                    ),
                )
                val viewport = LpViewport(widthDp = 1024, heightDp = 700)
                DesktopWorkspaceShell(state = state) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background),
                    ) {
                        FloaterWindowFrame(
                            panelId = "inventory",
                            title = "Inventory",
                            rect = LpRect(xDp = 360, yDp = 44, widthDp = 340, heightDp = 260),
                            viewport = viewport,
                            stackIndex = 1,
                            isFocused = false,
                            shaded = false,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "My Inventory · 1,420 items",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "Calling Cards · Landmarks · Outfits · Scripts",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        FloaterWindowFrame(
                            panelId = "chat",
                            title = "Nearby Chat",
                            rect = LpRect(xDp = 24, yDp = 24, widthDp = 320, heightDp = 280),
                            viewport = viewport,
                            stackIndex = 2,
                            isFocused = true,
                            shaded = false,
                            canMinimise = true,
                            canClose = true,
                            onFocus = {},
                            onRectChange = {},
                            onToggleShade = {},
                            onMinimise = {},
                            onClose = {},
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "Aria Linden: Welcome to Ahern sandbox.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = "You: Sharp 0dp Metro tiles active.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        DesktopCameraHud(
                            camMode = CameraMode.ORBIT,
                            onAction = {},
                            onClose = {},
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(12.dp),
                        )
                    }
                }
            }
        }
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMetroDesktopChromeDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroDesktopChromeFixture(host = host, light = false)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMetroDesktopChromeLight() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroDesktopChromeFixture(host = host, light = true)
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMetroDesktopWorkspaceDark() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroDesktopWorkspaceFixture(
                host = host,
                palette = Palettes.byKey("metro"),
            )
        }
        captureRootSnapshot(frameCount = 6)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpMetroDesktopWorkspaceFrutigerAeroPalette() {
        val host = ApplicationProvider.getApplicationContext<TestLinkpointApp>().host
        seedDeterministicLiveTilesHost(host)
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            MetroDesktopWorkspaceFixture(
                host = host,
                palette = Palettes.byKey("aero"),
            )
        }
        captureRootSnapshot(frameCount = 6)
    }

    private companion object {
        const val FIXED_TIMESTAMP_MS = 1_700_000_000_000L
        val CHAT_SENDER_ID: UUID = UUID.fromString("30000000-0000-4000-8000-000000000104")
        val AVATAR_GUIDE_ID: UUID = UUID.fromString("30000000-0000-4000-8000-000000000105")

        val SNAPSHOT_OPTIONS = RoborazziOptions(
            compareOptions = RoborazziOptions.CompareOptions(
                changeThreshold = 0.002f,
            ),
        )
    }
}
