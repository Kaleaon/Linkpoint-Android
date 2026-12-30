package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.inventory.NotecardEmbeddedItem
import app.linkpoint.core.model.AvatarPickSummary
import app.linkpoint.core.model.AvatarProfile
import app.linkpoint.core.model.ChatEntry
import app.linkpoint.core.model.ChatKind
import app.linkpoint.viewer.ScreenSubViewRegistry
import app.linkpoint.viewer.TestLinkpointApp
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LayoutPacks
import app.linkpoint.viewer.theme.LinkpointTheme
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.PaletteDef
import app.linkpoint.viewer.theme.Palettes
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

object PressVisualSnapshotSpec : DefaultRoborazziVisualSnapshotSpec(
    suiteClassName = "PressVisualSnapshotTest",
    testMethodNames = listOf(
        "compactPhone360dpPressEditorialShell",
        "compactPhone360dpPressEditorialShellHighContrast",
        "compactPhone360dpPressEditorialShellLight",
        "standardPhone412dpPressChatScreen",
        "standardPhone412dpPressChatScreenHighContrast",
        "standardPhone412dpPressChatScreenLight",
        "standardPhone412dpPressProfileScreen",
        "tablet1024dpPressChatScreen",
        "tablet1024dpPressEditorialShell",
        "tablet1024dpPressEditorialShellHighContrast",
        "tablet1024dpPressEditorialShellLight",
        "tablet1024dpPressNotecardReader",
    ),
)

/**
 * Deterministic Roborazzi visual snapshot tests for the Press editorial layout's core reading and
 * chrome surfaces.
 *
 * Baseline environment:
 * - Pinned to Linux JVM (`ubuntu-latest` CI runners) with Robolectric SDK 35 and native graphics
 *   (`@GraphicsMode(GraphicsMode.Mode.NATIVE)`).
 * - Uses a 1% perceptual diff threshold (`changeThreshold = 0.01f`) to absorb sub-pixel font
 *   antialiasing differences across host JVMs while catching layout clipping, reading-measure,
 *   serif masthead, and rule regressions.
 *
 * Local commands:
 * - Record / update Press golden PNGs under `app/src/test/snapshots/`:
 *   `./gradlew :app:recordRoborazziDebug --tests "*PressVisualSnapshotTest" --dependency-verification=strict`
 * - Verify against committed Press golden PNGs:
 *   `./gradlew :app:verifyRoborazziDebug --tests "*PressVisualSnapshotTest" --dependency-verification=strict`
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PressVisualSnapshotTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val composeRule = createComposeRule()

    @get:Rule
    val testName = TestName()

    private val pressPack by lazy { LayoutPacks.byKey("press") }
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
        val configName = PressVisualSnapshotSpec.invariantConfigNameForTest(testName.methodName)
        VisualSnapshotTestSupport.captureAndAssertSurfaceInvariants(
            composeRule = composeRule,
            surfaceId = configName,
            configName = configName,
            useDialogRootIfPresent = true,
        )
    }

    @Composable
    private fun makePressShellState(
        host: ViewerHost,
        isWide: Boolean,
        selected: NavDestination,
    ): ShellChromeState = ShellChromeState(
        title = "Local Chat",
        subtitle = "Welcome Island · 128,128",
        balance = "L$1,250",
        isWide = isWide,
        snack = SnackbarHostState(),
        host = host,
        onOpenBalance = {},
        onOpenMyProfile = {},
        onOpenAppearance = {},
        onLogout = {},
        selectedDestination = selected,
        onSelectDestination = {},
        layout = LocalLinkpointLayout.current,
        look = LocalLinkpointLook.current,
    )

    @Suppress("UNCHECKED_CAST")
    private fun <T> setSessionFlow(session: ViewerSession, fieldName: String, value: T) {
        val field = ViewerSession::class.java.getDeclaredField(fieldName)
        field.isAccessible = true
        val flow = field.get(session) as MutableStateFlow<T>
        flow.value = value
    }

    private fun setSessionSelfId(session: ViewerSession, selfId: UUID) {
        val field = ViewerSession::class.java.getDeclaredField("agentIdBacking")
        field.isAccessible = true
        field.set(session, selfId)
    }

    private fun renderCompactPressEditorialShell(
        palette: PaletteDef = Palettes.ALL.first(),
        highContrastOverride: Boolean? = null,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = pressPack,
                highContrastOverride = highContrastOverride,
            ) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.BOTTOM_EDITORIAL,
                    state = makePressShellState(
                        host = app.host,
                        isWide = false,
                        selected = NavDestination.CHAT,
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = "Morning Dispatch",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "Press editorial shell chrome on compact phone width with serif masthead, double editorial rule, and bottom index strip.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    private fun renderWidePressEditorialShell(
        palette: PaletteDef = Palettes.ALL.first(),
        highContrastOverride: Boolean? = null,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = pressPack,
                highContrastOverride = highContrastOverride,
            ) {
                LinkpointNavChromeShell(
                    navChrome = NavChrome.BOTTOM_EDITORIAL,
                    state = makePressShellState(
                        host = app.host,
                        isWide = true,
                        selected = NavDestination.CHAT,
                    ),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "Morning Dispatch",
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text(
                            text = "Press editorial shell chrome on wide tablet layout with left contents rail, ruled index items, and serif masthead.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
        captureRootSnapshot()
    }

    private fun renderPhonePressChatScreen(
        palette: PaletteDef = Palettes.ALL.first(),
        highContrastOverride: Boolean? = null,
    ) {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, TEST_AVATAR_ID)
        host.setChatLogsEnabled(false)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.LOCAL,
                    fromId = PEER_ELENA_ID,
                    fromName = "Elena Vance",
                    text = "Welcome to the Press reading salon at Sandbox Cordova.",
                    timestampMs = 1_700_000_000_000L,
                ),
                ChatEntry(
                    id = 2L,
                    kind = ChatKind.LOCAL,
                    fromId = TEST_AVATAR_ID,
                    fromName = "You",
                    text = "Checking the serif mastheads and ruled transcript spacing.",
                    timestampMs = 1_700_000_060_000L,
                    outgoing = true,
                ),
                ChatEntry(
                    id = 3L,
                    kind = ChatKind.LOCAL,
                    fromId = PEER_MARCUS_ID,
                    fromName = "Marcus Thorne",
                    text = "Meet at secondlife://Sandbox Cordova/128/128/25",
                    timestampMs = 1_700_000_120_000L,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(
                palette = palette,
                layout = pressPack,
                highContrastOverride = highContrastOverride,
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ChatScreen(host = host)
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPressEditorialShell() {
        renderCompactPressEditorialShell()
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPressEditorialShellLight() {
        renderCompactPressEditorialShell(palette = Palettes.byKey("paper"))
    }

    @Test
    @Config(qualifiers = "w360dp-h800dp")
    fun compactPhone360dpPressEditorialShellHighContrast() {
        renderCompactPressEditorialShell(highContrastOverride = true)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpPressEditorialShell() {
        renderWidePressEditorialShell()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpPressEditorialShellLight() {
        renderWidePressEditorialShell(palette = Palettes.byKey("paper"))
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpPressEditorialShellHighContrast() {
        renderWidePressEditorialShell(highContrastOverride = true)
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun standardPhone412dpPressChatScreen() {
        renderPhonePressChatScreen()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun standardPhone412dpPressChatScreenLight() {
        renderPhonePressChatScreen(palette = Palettes.byKey("paper"))
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun standardPhone412dpPressChatScreenHighContrast() {
        renderPhonePressChatScreen(highContrastOverride = true)
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpPressChatScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        val host = app.host
        setSessionSelfId(host.session, TEST_AVATAR_ID)
        host.setChatLogsEnabled(false)
        setSessionFlow(
            host.session,
            "_chat",
            listOf(
                ChatEntry(
                    id = 1L,
                    kind = ChatKind.LOCAL,
                    fromId = PEER_ELENA_ID,
                    fromName = "Elena Vance",
                    text = "Welcome to the Press reading salon at Sandbox Cordova.",
                    timestampMs = 1_700_000_000_000L,
                ),
                ChatEntry(
                    id = 2L,
                    kind = ChatKind.LOCAL,
                    fromId = TEST_AVATAR_ID,
                    fromName = "You",
                    text = "Checking the 520dp reading measure across transcript and composer.",
                    timestampMs = 1_700_000_060_000L,
                    outgoing = true,
                ),
                ChatEntry(
                    id = 3L,
                    kind = ChatKind.LOCAL,
                    fromId = PEER_MARCUS_ID,
                    fromName = "Marcus Thorne",
                    text = "Meet at secondlife://Sandbox Cordova/128/128/25",
                    timestampMs = 1_700_000_120_000L,
                ),
            ),
        )
        host.subViews.select(ScreenSubViewRegistry.SCREEN_CHAT, "local")

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ChatScreen(host = host)
                }
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w1024dp-h768dp-land")
    fun tablet1024dpPressNotecardReader() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                NotecardReaderBottomSheet(
                    notecardKey = "press-note-1",
                    title = "Field Guide to Sandbox Cordova",
                    loading = false,
                    error = null,
                    body =
                    "Press sets long-form reading surfaces to a comfortable 520dp measure " +
                        "framed by serif mastheads and crisp editorial bottom rules.\n\n" +
                        "Use the landmark below to visit the courtyard pavilion or inspect " +
                        "attached region dispatches directly from this reader.",
                    embeddedItems = listOf(
                        NotecardEmbeddedItem(
                            extCharIndex = 0,
                            itemId = SAMPLE_ITEM_ID,
                            name = "Cordova Courtyard Landmark",
                            description = "Public arrival point",
                            assetType = 3,
                            invType = 3,
                        ),
                    ),
                    canEdit = false,
                    onDismiss = {},
                    onRetryLoad = {},
                    onEdit = {},
                    onTeleportSlurl = {},
                    onCopyItem = {},
                )
            }
        }
        captureRootSnapshot()
    }

    @Test
    @Config(qualifiers = "w412dp-h915dp-port")
    fun standardPhone412dpPressProfileScreen() {
        val app = ApplicationProvider.getApplicationContext<TestLinkpointApp>()
        app.host.subViews.select(ScreenSubViewRegistry.SCREEN_PROFILE, "2nd_life")

        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            LinkpointTheme(palette = Palettes.ALL.first(), layout = pressPack) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background,
                ) {
                    ProfileScreen(
                        host = app.host,
                        selfIdOverride = TEST_AVATAR_ID,
                        loadProfile = { SAMPLE_PROFILE },
                        loadPicks = { SAMPLE_PICKS },
                    )
                }
            }
        }
        captureRootSnapshot(frameCount = 6, settleTimeMs = 200L)
    }

    private companion object {
        val TEST_AVATAR_ID: UUID = UUID.fromString("11111111-2222-3333-4444-555555555555")
        val PEER_ELENA_ID: UUID = UUID.fromString("22222222-3333-4444-5555-666666666666")
        val PEER_MARCUS_ID: UUID = UUID.fromString("33333333-4444-5555-6666-777777777777")
        val SAMPLE_ITEM_ID: UUID = UUID.fromString("44444444-5555-6666-7777-888888888888")
        val SAMPLE_PICK_ID: UUID = UUID.fromString("55555555-6666-7777-8888-999999999999")

        val SAMPLE_PROFILE = AvatarProfile(
            id = TEST_AVATAR_ID,
            about = "Architect of quiet virtual reading rooms, archival notecards, and open-grid pavilions.",
            bornOn = "04/12/2018",
            partnerId = null,
            profileUrl = "https://example.org/aria",
            flags = 0L,
        )

        val SAMPLE_PICKS = listOf(
            AvatarPickSummary(
                pickId = SAMPLE_PICK_ID,
                name = "Cordova Reading Pavilion",
            ),
        )
    }
}
